package com.worldshaper.bookworm.core.reading

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.min

/** How pages change while reading. */
enum class PageTurn(val label: String) {
    CURL("Curl"),
    SLIDE("Slide"),
    FADE("Fade"),
    NONE("Instant"),
    SCROLL("Scroll down");

    /** One page at a time (everything but continuous scrolling). */
    val paged: Boolean get() = this != SCROLL
}

/**
 * A page curling over a cylinder, the way paper does when you lift its corner.
 *
 * The page covers 0..[width] × 0..[height]. The corner at ([cornerX], [cornerY]) has been lifted and carried to
 * ([touchX], [touchY]). The paper lies flat up to a line, then wraps around a cylinder of [radius] lying on that line,
 * and what has gone over the top lies flat again, back side up, on the page. ([dirX], [dirY]) points across the line
 * from the flat part towards the lifted edge; ([originX], [originY]) is on the line.
 *
 * With `maxRadius = 0` this is a plain fold: the line is halfway between the corner and the touch.
 */
class Curl(
    val width: Float, val height: Float,
    val cornerX: Float, val cornerY: Float,
    val touchX: Float, val touchY: Float,
    maxRadius: Float,
) {
    val dirX: Float
    val dirY: Float
    val originX: Float
    val originY: Float
    val radius: Float

    /** False while the corner is still where it started (nothing to draw but the flat page). */
    val lifted: Boolean

    init {
        val vx = cornerX - touchX
        val vy = cornerY - touchY
        val len = hypot(vx, vy)
        lifted = len >= 0.5f
        if (!lifted) {
            dirX = 1f; dirY = 0f; radius = 0f
            originX = cornerX + width; originY = cornerY
        } else {
            dirX = vx / len; dirY = vy / len
            // a small lift makes a small curl; it never gets fatter than maxRadius
            radius = min(maxRadius, len / PI.toFloat())
            val reach = (len + PI.toFloat() * radius) / 2 // how far the corner is from the line, along the paper
            originX = cornerX - dirX * reach
            originY = cornerY - dirY * reach
        }
    }

    /** What is seen at a point of the screen. */
    sealed interface Seen {
        /** The paper's printed side, showing the point ([x], [y]) of the page; [shade] darkens it on the curl. */
        data class Front(val x: Float, val y: Float, val shade: Float) : Seen
        /** The paper's back, at the point ([x], [y]) of the page (seen through, mirrored). */
        data class Back(val x: Float, val y: Float, val shade: Float) : Seen
        /** No paper here: the page underneath shows. */
        data object Nothing : Seen
    }

    /** Signed distance of a point from the line, positive towards the lifted edge. */
    fun across(x: Float, y: Float): Float = (x - originX) * dirX + (y - originY) * dirY

    // half a pixel of slack, so the very corner isn't lost to rounding
    private fun inside(x: Float, y: Float) = x >= -0.5f && y >= -0.5f && x <= width + 0.5f && y <= height + 0.5f

    /** The same sums as the curl shader, for tests and for drawing without one. */
    fun at(x: Float, y: Float): Seen {
        if (!lifted) return if (inside(x, y)) Seen.Front(x, y, 1f) else Seen.Nothing
        val d = across(x, y)
        val r = radius
        // the back is on top: over the cylinder's crown, or lying flat after it
        if (d < r) {
            val s = if (d >= 0f) r * (PI.toFloat() - asin((d / r).coerceIn(-1f, 1f))) else PI.toFloat() * r - d
            val sx = x + dirX * (s - d)
            val sy = y + dirY * (s - d)
            if (inside(sx, sy)) return Seen.Back(sx, sy, if (d >= 0f && r > 0f) 0.82f + 0.18f * (1f - d / r) else 1f)
        }
        if (d >= 0f && d < r) {
            val s = r * asin(d / r)
            val sx = x + dirX * (s - d)
            val sy = y + dirY * (s - d)
            if (inside(sx, sy)) {
                val k = d / r
                return Seen.Front(sx, sy, 1f - 0.35f * k * k * k)
            }
        }
        if (d < 0f && inside(x, y)) return Seen.Front(x, y, 1f)
        return Seen.Nothing
    }

    /** How far through the turn this is: 0 with the page flat, 1 when it has gone over entirely. */
    val amount: Float get() = ((cornerX - touchX) / (2 * width)).coerceIn(0f, 1f)

    /**
     * The page's outline cut along the line: the part that stays flat ([flat] true) or the part that is lifted.
     * As x, y pairs, for clipping a plain fold.
     */
    fun side(flat: Boolean): FloatArray {
        val corners = floatArrayOf(0f, 0f, width, 0f, width, height, 0f, height)
        val out = ArrayList<Float>(12)
        fun keep(d: Float) = if (flat) d <= 0f else d >= 0f
        for (i in 0 until 4) {
            val ax = corners[i * 2]; val ay = corners[i * 2 + 1]
            val bx = corners[(i * 2 + 2) % 8]; val by = corners[(i * 2 + 3) % 8]
            val da = across(ax, ay); val db = across(bx, by)
            if (keep(da)) { out += ax; out += ay }
            if ((da < 0f) != (db < 0f) && da != db) {
                val t = da / (da - db)
                out += ax + (bx - ax) * t; out += ay + (by - ay) * t
            }
        }
        return out.toFloatArray()
    }

    companion object {
        /**
         * Where the lifted corner goes while turning a page by tap or key: from the corner, up and over to the far
         * side, along a gentle arc. [t] runs 0..1.
         */
        fun path(width: Float, height: Float, cornerY: Float, t: Float): Pair<Float, Float> {
            val x = width - 2 * width * t
            val lift = height * 0.16f * kotlin.math.sin(PI.toFloat() * t)
            val y = if (cornerY >= height / 2) cornerY - lift else cornerY + lift
            return x to y
        }

        /** Keeps a dragged corner within reach of the spine, so the paper is never stretched. */
        fun reach(width: Float, cornerY: Float, x: Float, y: Float): Pair<Float, Float> {
            val dy = y - cornerY
            val dist = hypot(x, dy)
            return if (dist <= width || dist == 0f) x to y else (x * width / dist) to (cornerY + dy * width / dist)
        }
    }
}
