package com.worldshaper.bookworm.core.cover

/**
 * Which of a book's first pages is its cover. Blank leaves at the front are passed over; a book that opens with text
 * alone (a title page, a licence, chapter one) has no cover of its own and gets a generated one instead.
 *
 * Pages are looked at as drawn on white, like a thumbnail, about 400 pixels wide. The page is averaged down to about
 * 60 pixels across first: text then fades into a faint grey, while pictures, photos and solid colour keep their
 * tones, which is what tells a cover from a page of print.
 */
object CoverFinder {
    /** How many pages from the start are looked at. */
    const val PAGES = 6

    enum class Kind { BLANK, TEXT, PICTURE }

    /** What a page looks like: its [kind], and how much of it is picture (0..1). */
    data class Look(val kind: Kind, val picture: Float)

    /** A picture page that follows text must fill this much of the page to count as the cover (not a figure). */
    const val FULL_PAGE = 0.35f
    /** Less picture than this and a page is print. */
    const val SOME_PICTURE = 0.05f

    /**
     * The cover among the first pages, given what each looks like in order, or null when there is none. The answer
     * for the first few pages never changes when more are added, so the caller can stop at the first answer.
     */
    fun choose(looks: List<Look>): Int? {
        var afterText = false
        for ((i, l) in looks.withIndex()) {
            if (i >= PAGES) break
            when (l.kind) {
                Kind.BLANK -> {}
                Kind.TEXT -> afterText = true
                // the first page with something on it is a picture: the cover. After text (a library's notice,
                // a title page) only a page filled by a picture is the cover, not a figure in the text.
                Kind.PICTURE -> if (!afterText || l.picture >= FULL_PAGE) return i
            }
        }
        return null
    }

    /** What the page [argb] ([width] × [height], drawn on white) looks like. */
    fun look(argb: IntArray, width: Int, height: Int): Look {
        if (width < 8 || height < 8) return Look(Kind.BLANK, 0f)
        // the inner part only: scanners leave dark bands along the edges, and a cover's picture fills the middle
        val x0 = width / 20; val x1 = width - width / 20
        val y0 = height / 20; val y1 = height - height / 20
        val bg = background(argb, width, x0, y0, x1, y1)
        val bgLum = lum(bg)
        val paper = bgLum >= 150 && chroma(bg) <= 70
        if (!paper) return Look(Kind.PICTURE, 1f)  // a coloured or dark page: a cover, or a picture filling the page

        // anything printed at all? (at full size, where even small text shows)
        var ink = 0
        var all = 0
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) {
            all++
            if (distance(argb[y * width + x], bg) > 60) ink++
        }
        if (ink < all * 0.003f) return Look(Kind.BLANK, 0f)

        // averaged down: what still stands out from the paper is picture
        val block = (width / 60).coerceAtLeast(1)
        var marked = 0
        var blocks = 0
        var by = y0
        while (by + block <= y1) {
            var bx = x0
            while (bx + block <= x1) {
                var r = 0; var g = 0; var b = 0
                for (yy in by until by + block) for (xx in bx until bx + block) {
                    val c = argb[yy * width + xx]
                    r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                }
                val n = block * block
                val avg = (r / n shl 16) or (g / n shl 8) or (b / n)
                blocks++
                val dl = kotlin.math.abs(lum(avg) - bgLum)
                if (dl > 90 || (chroma(avg) > 60 && distance(avg, bg) > 60)) marked++
                bx += block
            }
            by += block
        }
        val picture = if (blocks == 0) 0f else marked.toFloat() / blocks
        return Look(if (picture >= SOME_PICTURE) Kind.PICTURE else Kind.TEXT, picture)
    }

    /** The commonest colour of the part, as the middle of its bin (4 bits a channel). */
    private fun background(argb: IntArray, width: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        val bins = IntArray(4096)
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) {
            val c = argb[y * width + x]
            bins[((c shr 12) and 0xF00) or ((c shr 8) and 0xF0) or ((c shr 4) and 0xF)]++
        }
        var best = 0
        for (i in bins.indices) if (bins[i] > bins[best]) best = i
        val r = ((best shr 8) and 0xF) * 17
        val g = ((best shr 4) and 0xF) * 17
        val b = (best and 0xF) * 17
        return (r shl 16) or (g shl 8) or b
    }

    private fun lum(c: Int): Int = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    private fun chroma(c: Int): Int {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    /** The largest difference in any channel. */
    private fun distance(a: Int, b: Int): Int = maxOf(
        kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
        kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
        kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
    )
}
