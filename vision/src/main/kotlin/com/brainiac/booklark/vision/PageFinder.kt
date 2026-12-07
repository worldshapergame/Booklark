package com.brainiac.booklark.vision

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Finds a page in a photo: the paper, lighter than what it lies on, its outline fitted with four straight sides, so
 * that a thumb over an edge or a curled corner doesn't pull the corners in. [find] looks at a small copy of the photo
 * and is quick enough for every frame the camera shows; [refine] then puts the sides on the page's edges in the
 * photo itself, for the picture that is kept.
 *
 * Coordinates are continuous: pixel (x, y) covers x to x + 1 and y to y + 1, as [Raster.warped] takes them.
 */
object PageFinder {
    /** Where the page is, in the photo's coordinates, and how sure the finder is of it (0 to 1). */
    /**
     * A page found: its outline as four sides, how sure that is, and how far its edges [bow] away from those sides
     * (as a share of a side's length), which a page curving up to a book's spine does and a flat sheet doesn't.
     */
    data class Found(val quad: Quad, val confidence: Float, val bow: Float = 0f) {
        /** Curved enough to need flattening ([Flattener]) as well as straightening. */
        val bent: Boolean get() = bow > BENT
    }

    /** How far a page's edges may bow from straight (as a share of a side) before it is taken as bent. */
    const val BENT = 0.02f

    /** The size the photo is looked at by [find], on its longer side. */
    const val WORK = 360

    /** The size [refine] looks at the photo, on its longer side. */
    const val FINE = 1400

    /** A page smaller than this share of the photo isn't looked for. */
    private const val MIN_SHARE = 0.12f

    /** The page in [photo], or null when nothing in it looks like one. */
    fun find(photo: Raster): Found? {
        val small = photo.fitted(WORK, WORK)
        val w = small.width
        val h = small.height
        val lum = blur(blur(small.luminance(), w, h), w, h)
        val level = otsu(lum)
        val region = largest(BooleanArray(w * h) { lum[it] > level }, w, h) ?: return null
        if (region.size < w * h * MIN_SHARE) return null
        val edge = outline(region, w, h)
        val hull = Shapes.hull(edge)
        if (hull.size < 4) return null
        val rough = largestQuad(simplified(hull, 0.01f * perimeter(hull))) ?: return null
        val quad = fitted(rough, edge) ?: rough
        val area = area(quad)
        if (area < w * h * MIN_SHARE || !convex(quad)) return null
        // corners far outside the photo mean the sides were fitted to something that isn't a page's edge
        val slack = 0.1f * max(w, h)
        if (quad.corners.any { it.x < -slack || it.y < -slack || it.x > w + slack || it.y > h + slack }) return null
        val straight = straightness(quad, edge)
        val covered = (area(hull) / area).coerceAtMost(1f)
        val contrast = contrast(lum, w, h, quad)
        val confidence = (straight * covered * min(1f, contrast / 40f)).coerceIn(0f, 1f)
        val sx = photo.width.toFloat() / w
        val sy = photo.height.toFloat() / h
        return Found(quad.scaled(sx, sy), confidence, bow(quad, edge))
    }

    /**
     * How far [edge] bows away from [quad]'s sides: for each side, the outline's points nearest it (leaving out its
     * ends, where the corners round off) are measured from it, and the one at four fifths of the way, so that a thumb
     * over the edge or a nick doesn't count, as a share of the side's length. The most of the four sides.
     */
    private fun bow(quad: Quad, edge: List<Point>): Float {
        val c = quad.corners
        val off = Array(4) { ArrayList<Float>() }
        for (p in edge) {
            var side = -1
            var nearest = Float.MAX_VALUE
            for (s in 0 until 4) {
                val d = distanceToSegment(p, c[s], c[(s + 1) % 4])
                if (d < nearest) { nearest = d; side = s }
            }
            val a = c[side]
            val b = c[(side + 1) % 4]
            val len = a.distance(b)
            if (len < 8f) continue
            val t = ((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)) / (len * len)
            if (t > 0.1f && t < 0.9f) off[side] += nearest / len
        }
        return off.filter { it.size >= 8 }.maxOfOrNull { d -> d.sorted()[(d.size * 4 / 5).coerceAtMost(d.size - 1)] } ?: 0f
    }

    /**
     * [quad], found by [find], with each side moved onto the strongest dark-to-light edge near it in [photo] and the
     * corners put where those sides meet. A side with too few clear edge points nearby stays where it was.
     */
    fun refine(photo: Raster, quad: Quad): Quad {
        val mid = photo.fitted(FINE, FINE)
        val w = mid.width
        val h = mid.height
        val sx = photo.width.toFloat() / w
        val sy = photo.height.toFloat() / h
        val q = quad.scaled(1 / sx, 1 / sy)
        val lum = mid.luminance()
        // as far as find() can be off: a couple of its pixels
        val reach = max(4f, 2.5f * max(w, h) / WORK)
        val c = q.corners
        val centre = Point(c.sumOf { it.x.toDouble() }.toFloat() / 4, c.sumOf { it.y.toDouble() }.toFloat() / 4)
        val lines = arrayOfNulls<DoubleArray>(4)
        for (s in 0 until 4) {
            val a = c[s]
            val b = c[(s + 1) % 4]
            val len = a.distance(b)
            if (len < 8f) continue
            val ux = (b.x - a.x) / len
            val uy = (b.y - a.y) / len
            // the normal pointing into the page
            var nx = -uy
            var ny = ux
            val m = a.towards(b, 0.5f)
            if ((centre.x - m.x) * nx + (centre.y - m.y) * ny < 0) { nx = -nx; ny = -ny }
            val found = ArrayList<Point>()
            val samples = 48
            for (i in 0 until samples) {
                val t = 0.08f + 0.84f * i / (samples - 1)
                val p = a.towards(b, t)
                val at = strongestEdge(lum, w, h, p, nx, ny, reach) ?: continue
                found += Point(p.x + nx * at, p.y + ny * at)
            }
            if (found.size < samples / 3) continue
            lines[s] = robustLine(found)
        }
        val out = ArrayList<Point>(4)
        for (s in 0 until 4) {
            val before = lines[(s + 3) % 4]
            val after = lines[s]
            val corner = if (before != null && after != null) meet(before, after) else null
            // a corner that moved further than the sides could have is a bad fit: keep the old one
            out += if (corner != null && corner.distance(c[s]) <= reach * 3) corner else c[s]
        }
        return Quad(out[0], out[1], out[2], out[3]).scaled(sx, sy)
    }

    /**
     * Along the normal ([nx], [ny]) from [p], within [reach] either way: where the picture goes most steeply from dark
     * (outside) to light (inside), to a fraction of a pixel, or null when there is no clear edge.
     */
    private fun strongestEdge(lum: IntArray, w: Int, h: Int, p: Point, nx: Float, ny: Float, reach: Float): Float? {
        val step = 0.5f
        val n = (2 * reach / step).toInt() + 1
        val v = FloatArray(n + 2)
        for (i in 0 until n + 2) {
            val d = -reach + (i - 1) * step
            v[i] = bilinear(lum, w, h, p.x + nx * d, p.y + ny * d)
        }
        var best = 0
        var bestRise = 0f
        for (i in 1..n) {
            val rise = v[i + 1] - v[i - 1]
            if (rise > bestRise) { bestRise = rise; best = i }
        }
        if (bestRise < 12f) return null
        // a parabola through the rises either side puts the edge between samples
        val r0 = if (best > 1) v[best] - v[best - 2] else bestRise
        val r2 = if (best < n) v[best + 2] - v[best] else bestRise
        val denom = r0 - 2 * bestRise + r2
        val shift = if (denom < 0f) (0.5f * (r0 - r2) / denom).coerceIn(-0.5f, 0.5f) else 0f
        return -reach + (best - 1 + shift) * step
    }

    private fun bilinear(lum: IntArray, w: Int, h: Int, x: Float, y: Float): Float {
        // continuous coordinates: pixel centres are at +0.5
        val fx = (x - 0.5f).coerceIn(0f, (w - 1).toFloat())
        val fy = (y - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val x0 = floor(fx).toInt().coerceAtMost(w - 2).coerceAtLeast(0)
        val y0 = floor(fy).toInt().coerceAtMost(h - 2).coerceAtLeast(0)
        val ax = fx - x0
        val ay = fy - y0
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val top = lum[y0 * w + x0] * (1 - ax) + lum[y0 * w + x1] * ax
        val bottom = lum[y1 * w + x0] * (1 - ax) + lum[y1 * w + x1] * ax
        return top * (1 - ay) + bottom * ay
    }

    /** [lum] softened with a 3×3 box, which takes the grain of the camera and the small print out. */
    private fun blur(lum: IntArray, w: Int, h: Int): IntArray = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        var sum = 0
        var n = 0
        for (dy in -1..1) for (dx in -1..1) {
            val xx = x + dx
            val yy = y + dy
            if (xx in 0 until w && yy in 0 until h) { sum += lum[yy * w + xx]; n++ }
        }
        sum / n
    }

    /** The level that best splits [lum] into dark and light (Otsu's method). */
    internal fun otsu(lum: IntArray): Int {
        val hist = IntArray(256)
        for (v in lum) hist[v.coerceIn(0, 255)]++
        val total = lum.size.toDouble()
        var sum = 0.0
        for (i in 0 until 256) sum += i * hist[i].toDouble()
        var sumB = 0.0
        var wB = 0.0
        var best = -1.0
        var level = 127
        for (i in 0 until 256) {
            wB += hist[i]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; level = i }
        }
        return level
    }

    /** The pixels of the biggest patch of [mask] (pixels touching at their sides), as indices. */
    private fun largest(mask: BooleanArray, w: Int, h: Int): IntArray? {
        val label = IntArray(w * h)
        val stack = IntArray(w * h)
        var bestLabel = 0
        var bestSize = 0
        var next = 0
        for (start in 0 until w * h) {
            if (!mask[start] || label[start] != 0) continue
            next++
            var top = 0
            var size = 0
            stack[top++] = start
            label[start] = next
            while (top > 0) {
                val i = stack[--top]
                size++
                val x = i % w
                if (x > 0 && mask[i - 1] && label[i - 1] == 0) { label[i - 1] = next; stack[top++] = i - 1 }
                if (x < w - 1 && mask[i + 1] && label[i + 1] == 0) { label[i + 1] = next; stack[top++] = i + 1 }
                if (i >= w && mask[i - w] && label[i - w] == 0) { label[i - w] = next; stack[top++] = i - w }
                if (i < w * (h - 1) && mask[i + w] && label[i + w] == 0) { label[i + w] = next; stack[top++] = i + w }
            }
            if (size > bestSize) { bestSize = size; bestLabel = next }
        }
        if (bestLabel == 0) return null
        var n = 0
        val out = IntArray(bestSize)
        for (i in 0 until w * h) if (label[i] == bestLabel) out[n++] = i
        return out
    }

    /** The outside of [region]: where each row and each column of it starts and ends, on the pixels' outer edges. */
    private fun outline(region: IntArray, w: Int, h: Int): List<Point> {
        val left = IntArray(h) { Int.MAX_VALUE }
        val right = IntArray(h) { -1 }
        val top = IntArray(w) { Int.MAX_VALUE }
        val bottom = IntArray(w) { -1 }
        for (i in region) {
            val x = i % w
            val y = i / w
            left[y] = min(left[y], x); right[y] = max(right[y], x)
            top[x] = min(top[x], y); bottom[x] = max(bottom[x], y)
        }
        val out = ArrayList<Point>()
        for (y in 0 until h) if (right[y] >= 0) {
            out += Point(left[y].toFloat(), y + 0.5f)
            out += Point(right[y] + 1f, y + 0.5f)
        }
        for (x in 0 until w) if (bottom[x] >= 0) {
            out += Point(x + 0.5f, top[x].toFloat())
            out += Point(x + 0.5f, bottom[x] + 1f)
        }
        return out
    }

    private fun perimeter(poly: List<Point>): Float {
        var s = 0f
        for (i in poly.indices) s += poly[i].distance(poly[(i + 1) % poly.size])
        return s
    }

    /**
     * The closed [poly] with the corners that hardly turn left out (Douglas and Peucker's way): no point of it is
     * further than [tolerance] from what is kept.
     */
    internal fun simplified(poly: List<Point>, tolerance: Float): List<Point> {
        if (poly.size <= 4) return poly
        // start from the two points furthest apart, which are surely kept
        var a = 0
        var b = 0
        var far = -1f
        for (i in poly.indices) {
            val d = poly[0].distance(poly[i])
            if (d > far) { far = d; b = i }
        }
        far = -1f
        for (i in poly.indices) {
            val d = poly[b].distance(poly[i])
            if (d > far) { far = d; a = i }
        }
        if (a > b) { val t = a; a = b; b = t }
        val keep = BooleanArray(poly.size)
        keep[a] = true
        keep[b] = true
        fun run(from: Int, to: Int) {
            // the points strictly between from and to, going forward round the polygon
            val n = poly.size
            val count = Math.floorMod(to - from, n)
            if (count < 2) return
            val p = poly[from]
            val q = poly[to]
            val len = p.distance(q)
            var worst = -1f
            var at = -1
            for (k in 1 until count) {
                val i = (from + k) % n
                val r = poly[i]
                val d = if (len < 1e-6f) r.distance(p) else abs((q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)) / len
                if (d > worst) { worst = d; at = i }
            }
            if (worst > tolerance) {
                keep[at] = true
                run(from, at)
                run(at, to)
            }
        }
        run(a, b)
        run(b, a)
        return poly.filterIndexed { i, _ -> keep[i] }
    }

    /** The biggest four-sided shape with its corners among [poly]'s points, ordered by [clockwise]. */
    internal fun largestQuad(poly: List<Point>): Quad? {
        val pts = if (poly.size > 40) simplified(poly, 0.02f * perimeter(poly)) else poly
        val n = pts.size
        if (n < 4) return null
        fun tri(a: Point, b: Point, c: Point) = abs((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)) / 2
        var best = 0f
        var corners: List<Point>? = null
        for (i in 0 until n) for (k in i + 2 until n) {
            // the best corner on each side of the diagonal from i to k
            var left = 0f
            var lp: Point? = null
            for (j in i + 1 until k) {
                val a = tri(pts[i], pts[j], pts[k])
                if (a > left) { left = a; lp = pts[j] }
            }
            var right = 0f
            var rp: Point? = null
            for (j in k + 1 until n + i) {
                val p = pts[j % n]
                val a = tri(pts[i], p, pts[k])
                if (a > right) { right = a; rp = p }
            }
            if (lp != null && rp != null && left + right > best) {
                best = left + right
                corners = listOf(pts[i], lp, pts[k], rp)
            }
        }
        return corners?.let(::clockwise)
    }

    /** Four corners in any order made into a quad going clockwise on the screen from the one nearest the top left. */
    fun clockwise(corners: List<Point>): Quad {
        require(corners.size == 4)
        val cx = corners.sumOf { it.x.toDouble() } / 4
        val cy = corners.sumOf { it.y.toDouble() } / 4
        val around = corners.sortedBy { atan2(it.y - cy, it.x - cx) }
        val first = around.indices.minBy { around[it].x + around[it].y }
        val o = List(4) { around[(first + it) % 4] }
        return Quad(o[0], o[1], o[2], o[3])
    }

    /**
     * [rough]'s sides fitted to the [edge] points near them, leaving out the ends (where corners curl or fingers hold
     * the page), with the corners put where the fitted sides meet. Null when a side has too few points.
     */
    private fun fitted(rough: Quad, edge: List<Point>): Quad? {
        val c = rough.corners
        val lines = ArrayList<DoubleArray>()
        for (s in 0 until 4) {
            val a = c[s]
            val b = c[(s + 1) % 4]
            val len = a.distance(b)
            if (len < 4f) return null
            val near = nearSide(a, b, edge, max(2f, len * 0.03f))
            if (near.size < 8) return null
            lines += robustLine(near)
        }
        val out = ArrayList<Point>()
        for (s in 0 until 4) out += meet(lines[(s + 3) % 4], lines[s]) ?: return null
        return Quad(out[0], out[1], out[2], out[3])
    }

    /** The [edge] points within [within] of the side from [a] to [b], and between a tenth and nine tenths along it. */
    private fun nearSide(a: Point, b: Point, edge: List<Point>, within: Float): List<Point> {
        val len = a.distance(b)
        val ux = (b.x - a.x) / len
        val uy = (b.y - a.y) / len
        return edge.filter { p ->
            val t = (p.x - a.x) * ux + (p.y - a.y) * uy
            val d = abs(-(p.x - a.x) * uy + (p.y - a.y) * ux)
            t > len * 0.1f && t < len * 0.9f && d < within
        }
    }

    /** How many of [edge]'s points lie on [quad]'s sides (within a pixel and a half), as a share of them. */
    private fun straightness(quad: Quad, edge: List<Point>): Float {
        if (edge.isEmpty()) return 0f
        val c = quad.corners
        var on = 0
        for (p in edge) {
            var nearest = Float.MAX_VALUE
            for (s in 0 until 4) nearest = min(nearest, distanceToSegment(p, c[s], c[(s + 1) % 4]))
            if (nearest <= 1.5f) on++
        }
        return on.toFloat() / edge.size
    }

    private fun distanceToSegment(p: Point, a: Point, b: Point): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val l2 = dx * dx + dy * dy
        if (l2 == 0f) return p.distance(a)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0f, 1f)
        return p.distance(Point(a.x + t * dx, a.y + t * dy))
    }

    /**
     * The straight line nearest [points], fitted twice: the second time without the points that were far off the
     * first (a finger, a shadow). As (a, b, c) with a x + b y = c and a² + b² = 1.
     */
    private fun robustLine(points: List<Point>): DoubleArray {
        var line = line(points)
        val residuals = points.map { abs(line[0] * it.x + line[1] * it.y - line[2]) }.sorted()
        val limit = max(0.75, 2.5 * residuals[residuals.size / 2])
        val kept = points.filter { abs(line[0] * it.x + line[1] * it.y - line[2]) <= limit }
        if (kept.size >= 3) line = line(kept)
        return line
    }

    private fun line(points: List<Point>): DoubleArray {
        val mx = points.sumOf { it.x.toDouble() } / points.size
        val my = points.sumOf { it.y.toDouble() } / points.size
        var sxx = 0.0
        var sxy = 0.0
        var syy = 0.0
        for (p in points) {
            val dx = p.x - mx
            val dy = p.y - my
            sxx += dx * dx; sxy += dx * dy; syy += dy * dy
        }
        // the line runs the way the points spread most; its normal is across that
        val theta = 0.5 * atan2(2 * sxy, sxx - syy)
        val nx = -sin(theta)
        val ny = cos(theta)
        return doubleArrayOf(nx, ny, nx * mx + ny * my)
    }

    private fun meet(l: DoubleArray, m: DoubleArray): Point? {
        val det = l[0] * m[1] - l[1] * m[0]
        if (abs(det) < 1e-6) return null
        return Point(((l[2] * m[1] - l[1] * m[2]) / det).toFloat(), ((l[0] * m[2] - l[2] * m[0]) / det).toFloat())
    }

    internal fun area(poly: List<Point>): Float {
        var s = 0f
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            s += a.x * b.y - b.x * a.y
        }
        return abs(s) / 2
    }

    private fun area(q: Quad) = area(q.corners)

    private fun convex(q: Quad): Boolean {
        val c = q.corners
        var sign = 0
        for (i in 0 until 4) {
            val a = c[i]
            val b = c[(i + 1) % 4]
            val d = c[(i + 2) % 4]
            val cross = (b.x - a.x) * (d.y - b.y) - (b.y - a.y) * (d.x - b.x)
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** How much lighter the page is, on average, than a band just outside it. */
    private fun contrast(lum: IntArray, w: Int, h: Int, q: Quad): Float {
        var inside = 0L
        var ni = 0
        var outside = 0L
        var no = 0
        val grown = grownAbout(q, 1.08f)
        val shrunk = grownAbout(q, 0.92f)
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            val px = x + 0.5f
            val py = y + 0.5f
            if (shrunk.contains(px, py)) { inside += lum[y * w + x]; ni++ }
            else if (!q.contains(px, py) && grown.contains(px, py)) { outside += lum[y * w + x]; no++ }
        }
        // a page that fills the photo has nothing round it to compare with: as sure as its edges are straight
        if (ni == 0 || no < 8) return 40f
        return inside.toFloat() / ni - outside.toFloat() / no
    }

    private fun grownAbout(q: Quad, k: Float): Quad {
        val cx = q.corners.sumOf { it.x.toDouble() }.toFloat() / 4
        val cy = q.corners.sumOf { it.y.toDouble() }.toFloat() / 4
        return q.map { Point(cx + (it.x - cx) * k, cy + (it.y - cy) * k) }
    }

    /**
     * The size of the flat page [quad] shows in a [photoWidth]×[photoHeight] photo, made smaller to fit [maxSide] on
     * its longer side. Its shape comes from the perspective of the quad seen by a camera pointing at the middle of
     * the photo (Zhang and He, "Whiteboard scanning and image enhancement", 2007), with a [focal] length in the photo's
     * pixels when the camera says what it is, or else as worked out from the quad itself, which needs both pairs of
     * sides to lean. When neither can be had, the quad's own longer sides give the shape. Its size never asks for more
     * detail than the photo has.
     */
    fun flatSize(quad: Quad, photoWidth: Int, photoHeight: Int, focal: Float? = null, maxSide: Int = 2400): Pair<Int, Int> {
        var w = max(quad.tl.distance(quad.tr), quad.bl.distance(quad.br))
        var h = max(quad.tl.distance(quad.bl), quad.tr.distance(quad.br))
        val ratio = shape(quad, photoWidth / 2.0, photoHeight / 2.0, focal?.toDouble())
        if (ratio != null && h > 0f) {
            if (w / h > ratio) w = (h * ratio).toFloat() else h = (w / ratio).toFloat()
        }
        val s = min(1f, maxSide / max(w, h))
        return max(1, (w * s).roundToInt()) to max(1, (h * s).roundToInt())
    }

    /**
     * The page's width over its height worked out from [quad]'s perspective about ([u0], [v0]), seen with a [focal]
     * length (worked out from the quad when null), or null.
     */
    internal fun shape(quad: Quad, u0: Double, v0: Double, focal: Double? = null): Double? {
        fun v(p: Point) = doubleArrayOf(p.x.toDouble(), p.y.toDouble(), 1.0)
        fun cross(a: DoubleArray, b: DoubleArray) =
            doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        val m1 = v(quad.tl)
        val m2 = v(quad.tr)
        val m3 = v(quad.bl)
        val m4 = v(quad.br)
        val k2 = dot(cross(m1, m4), m3) / dot(cross(m2, m4), m3)
        val k3 = dot(cross(m1, m4), m2) / dot(cross(m3, m4), m2)
        if (!k2.isFinite() || !k3.isFinite()) return null
        val n2 = DoubleArray(3) { k2 * m2[it] - m1[it] }
        val n3 = DoubleArray(3) { k3 * m3[it] - m1[it] }
        val f2 = if (focal != null) focal * focal else -((n2[0] * n3[0] - (n2[0] * n3[2] + n2[2] * n3[0]) * u0 + n2[2] * n3[2] * u0 * u0) +
            (n2[1] * n3[1] - (n2[1] * n3[2] + n2[2] * n3[1]) * v0 + n2[2] * n3[2] * v0 * v0)) / (n2[2] * n3[2])
        // with little perspective the focal length can't be told (nor is it needed): it comes out below nought, or
        // far shorter or longer than any phone camera's
        val size = 2 * max(u0, v0)
        if (!f2.isFinite() || f2 < (size * 0.2) * (size * 0.2) || f2 > (size * 50) * (size * 50)) return null
        // nᵀ (A A^T)⁻¹ n with A the camera's matrix [f 0 u0; 0 f v0; 0 0 1]
        fun norm(n: DoubleArray): Double {
            val x = n[0] - u0 * n[2]
            val y = n[1] - v0 * n[2]
            return (x * x + y * y) / f2 + n[2] * n[2]
        }
        val r = kotlin.math.sqrt(norm(n2) / norm(n3))
        return if (r.isFinite() && r in 0.1..10.0) r else null
    }
}
