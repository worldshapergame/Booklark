package com.brainiac.booklark.vision

import kotlin.math.max
import kotlin.math.roundToInt

/** What a picture in a book is, for deciding how to make it larger. */
object Pictures {
    enum class Kind {
        /** Pages of type, drawings, comics: few tones, flat colour, ink on paper. */
        TYPE_OR_DRAWING,

        /** Photographs and paintings: tones that run into each other. */
        PHOTOGRAPH,
    }

    /**
     * What [picture] is. Its colours are counted, coarsely (16 levels a channel) on a small copy: on a page of type,
     * a scan, a drawing or a comic the 16 commonest cover nearly all of it (paper, ink, a few flat colours; 0.87 and
     * more on shaded, noisy scans); a photograph's spread far wider (0.4 to 0.55 on public-domain test photos).
     */
    fun kind(picture: Raster): Kind = if (flatness(picture) >= FLAT) Kind.TYPE_OR_DRAWING else Kind.PHOTOGRAPH

    /** The share of [picture] the 16 commonest coarse colours cover. */
    fun flatness(picture: Raster): Float {
        val s = max(1.0, max(picture.width, picture.height) / 200.0)
        val small = if (s > 1.0) picture.scaled(max(1, (picture.width / s).roundToInt()), max(1, (picture.height / s).roundToInt())) else picture
        val counts = IntArray(4096)
        for (p in small.pixels) counts[(p shr 20 and 0xF) shl 8 or (p shr 12 and 0xF shl 4) or (p shr 4 and 0xF)]++
        counts.sortDescending()
        var top = 0
        for (i in 0 until 16) top += counts[i]
        return top.toFloat() / small.pixels.size
    }

    private const val FLAT = 0.7f
}

/**
 * How much larger to make a picture in a book: by how many pixels it has for the room it takes on its page. Pictures
 * with 200 pixels an inch or more are fine as they are; from 100 they are made twice as large, and below that four
 * times, so never past 400 an inch, nor past [MAX_PIXELS]. Small ones (rules, bullets, initials) are left alone, and
 * the faithful model leaves photographs as they are: it would paint them.
 */
object UpscalePlan {
    /** The most pixels a picture is made into: a whole page at 400 pixels an inch (A4 is 15.5 million). */
    const val MAX_PIXELS = 16_000_000L

    /** At least this many pixels across and down to be worth enhancing. */
    const val MIN_SIDE = 24

    /** 1 (leave it), 2 or 4, for a [width]×[height] picture drawn [widthPt]×[heightPt] points (1/72 inch) large. */
    fun factor(width: Int, height: Int, widthPt: Float, heightPt: Float): Int {
        if (width < MIN_SIDE || height < MIN_SIDE || widthPt <= 0f || heightPt <= 0f) return 1
        // the lower of the two directions: a picture stretched one way is short of pixels that way
        val ppi = minOf(width / (widthPt / 72f), height / (heightPt / 72f))
        val area = width.toLong() * height
        return when {
            ppi >= 200f -> 1
            ppi < 100f && area * 16 <= MAX_PIXELS -> 4
            area * 4 <= MAX_PIXELS -> 2
            else -> 1
        }
    }

    /** A picture as placed on its page: the box it covers, in points, and its pixels to the inch there. */
    class Placed(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val ppi: Float) {
        val area get() = max(0f, x1 - x0) * max(0f, y1 - y0)
    }

    /**
     * Whether picture [at] of a page's [placed] pictures (in the order they are drawn) is mostly under a later one
     * with far more pixels to the inch: the paper of a layered scan under its type, say. What shows there is the one
     * on top, so making the one below larger changes nothing that is seen.
     */
    fun hidden(placed: List<Placed>, at: Int): Boolean {
        val p = placed[at]
        if (p.area <= 0f) return false
        for (q in placed.subList(at + 1, placed.size)) {
            if (q.ppi < p.ppi * 1.5f) continue
            val w = minOf(p.x1, q.x1) - maxOf(p.x0, q.x0)
            val h = minOf(p.y1, q.y1) - maxOf(p.y0, q.y0)
            if (w > 0f && h > 0f && w * h >= p.area * 0.85f) return true
        }
        return false
    }

    /** Whether [model] is worth running on a picture that [looks] like this: the sharp one does photographs too. */
    fun worth(model: Upscaler.Kind, looks: Pictures.Kind): Boolean =
        model == Upscaler.Kind.SHARP || looks == Pictures.Kind.TYPE_OR_DRAWING
}
