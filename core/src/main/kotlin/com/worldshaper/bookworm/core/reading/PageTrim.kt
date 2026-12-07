package com.worldshaper.bookworm.core.reading

/** Finding where the print is on a page, to trim the blank margins around it. */
object PageTrim {
    /**
     * The box holding the ink of a page drawn on white, as `[x0, y0, x1, y1]` in pixels (end exclusive), or null for a
     * blank page. Lone specks are ignored, and so are the dark bands a scanner leaves along the edges.
     */
    fun inkBox(argb: IntArray, width: Int, height: Int): IntArray? {
        // first find the scanner's bands along the edges, then look for ink only inside them
        val (rows, cols) = counts(argb, width, 0, 0, width, height)
        val y = bands(rows, width) ?: return null
        val x = bands(cols, height) ?: return null
        val (r, c) = counts(argb, width, x.first, y.first, x.last + 1, y.last + 1)
        val ys = inked(r) ?: return null
        val xs = inked(c) ?: return null
        return intArrayOf(x.first + xs.first, y.first + ys.first, x.first + xs.last + 1, y.first + ys.last + 1)
    }

    /** Inked pixels per row and per column of the part x0..x1 × y0..y1. */
    private fun counts(argb: IntArray, width: Int, x0: Int, y0: Int, x1: Int, y1: Int): Pair<IntArray, IntArray> {
        val rows = IntArray(y1 - y0)
        val cols = IntArray(x1 - x0)
        for (y in y0 until y1) {
            val o = y * width
            for (x in x0 until x1) if (isInk(argb[o + x])) { rows[y - y0]++; cols[x - x0]++ }
        }
        return rows to cols
    }

    /** Dark enough, or coloured enough, to be printed matter rather than paper. */
    fun isInk(c: Int): Boolean {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        return (r * 299 + g * 587 + b * 114) / 1000 < 215 || max - min > 48
    }

    /** The lines left after stripping solid bands (mostly ink) touching either edge: a scanner's lid, a book's edge. */
    private fun bands(counts: IntArray, across: Int): IntRange? {
        val solid = across * 0.6
        var lo = 0
        var hi = counts.size - 1
        while (lo <= hi && counts[lo] > solid) lo++
        while (hi >= lo && counts[hi] > solid) hi--
        return if (lo > hi) null else lo..hi
    }

    /** First to last line with ink. A line needs two inked pixels to count, so a speck of dust doesn't stop the trim. */
    private fun inked(counts: IntArray): IntRange? {
        var lo = 0
        var hi = counts.size - 1
        while (lo <= hi && counts[lo] < 2) lo++
        while (hi >= lo && counts[hi] < 2) hi--
        return if (lo > hi) null else lo..hi
    }
}
