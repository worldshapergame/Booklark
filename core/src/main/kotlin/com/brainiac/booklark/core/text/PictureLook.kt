package com.brainiac.booklark.core.text

/** What a picture of a page shows, from its pixels. */
object PictureLook {
    /**
     * Whether [argb] pixels show nothing but paper: hardly any pixel stands out from the paper's tone (the commonest
     * one), as on a blank leaf of a scanned book, however yellowed or speckled.
     */
    fun blank(argb: IntArray): Boolean {
        if (argb.isEmpty()) return true
        val step = maxOf(1, argb.size / 200_000)
        val hist = IntArray(256)
        var n = 0
        for (i in argb.indices step step) { hist[luma(argb[i])]++; n++ }
        val paper = hist.indices.maxByOrNull { hist[it] } ?: 255
        // pixels well away from the paper's tone: ink, a picture's shapes
        var marked = 0
        for (v in hist.indices) if (kotlin.math.abs(v - paper) > 48) marked += hist[v]
        return marked < n * 0.004f
    }

    private fun luma(c: Int) = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
}
