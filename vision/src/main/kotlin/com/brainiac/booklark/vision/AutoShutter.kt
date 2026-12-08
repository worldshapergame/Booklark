package com.brainiac.booklark.vision

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Says when to take a page's picture while scanning with the camera: once a page has been found in the frames the
 * camera shows, clearly enough and big enough, and held still for a moment. A page just taken isn't taken again
 * while it lies there: the next is, once that page has gone from view a moment (a hand turning it) or what the camera
 * sees on it is no longer the same (another page).
 *
 * It is fed every frame looked at ([frame]): what [PageFinder.find] found in it, and the page's [look] there. Not safe
 * to use from several threads at once.
 */
class AutoShutter(
    /** How long a page must be held still before it is taken. */
    private val steadyMs: Long = 700,
    /** How far a corner may move, as a share of the frame's longer side, for the page to count as still. */
    private val still: Float = 0.02f,
    /** How sure the finder must be of the page. */
    private val sure: Float = 0.6f,
    /** How much of the frame the page must cover. */
    private val share: Float = 0.2f,
    /** How long a page must be out of view before the page taken may be taken again. */
    private val goneMs: Long = 300,
    /** Below this likeness ([alike]) what the camera sees is another page. */
    private val same: Float = 0.9f,
) {
    enum class Stage {
        /** No page in view (or not clearly). */
        LOOKING,
        /** A page, being held still: [State.steady] says how far along. */
        HOLD_STILL,
        /** Take it now. */
        TAKE,
        /** The page in view has been taken: waiting for the next. */
        TAKEN,
    }

    /** What the camera's view is at: its [stage], how far a page has been held still towards being taken (0 to 1). */
    data class State(val stage: Stage, val steady: Float = 0f)

    private var anchor: Quad? = null
    private var steadySince = -1L
    private var goneSince = -1L
    /** How the page last taken looked, while it may still be in view. */
    private var taken: FloatArray? = null

    /**
     * The next frame, seen at [atMs], [width]×[height]: the page [found] in it (null: none), and its [look] there
     * ([look] of the frame and the page). When the answer is [Stage.TAKE], the page counts as taken.
     */
    fun frame(found: PageFinder.Found?, width: Int, height: Int, look: FloatArray?, atMs: Long): State {
        val longer = max(width, height).toFloat()
        if (found == null || found.confidence < sure || area(found.quad) < share * width * height) {
            anchor = null
            steadySince = -1L
            if (goneSince < 0) goneSince = atMs
            if (atMs - goneSince >= goneMs) taken = null
            return State(Stage.LOOKING)
        }
        goneSince = -1L
        val t = taken
        if (t != null) {
            if (look == null || alike(look, t) >= same) {
                anchor = found.quad
                steadySince = atMs
                return State(Stage.TAKEN)
            }
            // another page lies there now
            taken = null
        }
        val a = anchor
        if (a == null || a.corners.zip(found.quad.corners).any { (p, q) -> p.distance(q) > still * longer }) {
            anchor = found.quad
            steadySince = atMs
        }
        val held = (atMs - steadySince).toFloat() / steadyMs
        if (held < 1f) return State(Stage.HOLD_STILL, held.coerceIn(0f, 1f))
        taken = look ?: FloatArray(0)
        return State(Stage.TAKE, 1f)
    }

    /** A page was taken by hand, looking like [look]: it isn't taken again while it lies there. */
    fun took(look: FloatArray?) {
        taken = look ?: FloatArray(0)
    }

    /** Starts again, as if nothing had been seen. */
    fun reset() {
        anchor = null
        steadySince = -1L
        goneSince = -1L
        taken = null
    }

    companion object {
        /** The size a page is looked at to tell it from another, across and down. */
        const val LOOK_W = 48
        const val LOOK_H = 64

        /**
         * How the page [quad] in [frame] looks, small: straightened to [LOOK_W]×[LOOK_H] and made even (its average
         * taken away and its spread made one), so that a change of light alone doesn't make it another page.
         */
        fun look(frame: Raster, quad: Quad): FloatArray {
            val lum = frame.warped(quad, LOOK_W, LOOK_H).luminance()
            val mean = lum.average().toFloat()
            var spread = 0f
            for (v in lum) spread += (v - mean) * (v - mean)
            spread = sqrt(spread / lum.size).coerceAtLeast(1f)
            return FloatArray(lum.size) { (lum[it] - mean) / spread }
        }

        /** How alike two looks are, from -1 to 1 (1: the same). A look of nothing is like nothing else. */
        fun alike(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || b.isEmpty() || a.size != b.size) return if (a.isEmpty() && b.isEmpty()) 1f else 0f
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s / a.size
        }

        private fun area(q: Quad): Float {
            val c = q.corners
            var s = 0f
            for (i in 0 until 4) {
                val p = c[i]
                val n = c[(i + 1) % 4]
                s += p.x * n.y - n.x * p.y
            }
            return abs(s) / 2
        }
    }
}
