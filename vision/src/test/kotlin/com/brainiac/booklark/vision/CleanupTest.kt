package com.brainiac.booklark.vision

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A photographed page's light evened out, and a two-page spread found and split. */
class CleanupTest {
    private fun font(size: Float) = Pages.font("DejaVuSerif.ttf", size).also { assumeTrue("No DejaVuSerif here", it != null) }!!

    private fun lum(c: Int) = 0.299 * (c shr 16 and 0xFF) + 0.587 * (c shr 8 and 0xFF) + 0.114 * (c and 0xFF)

    /** [picture] in a warm light that falls off to [dark] of itself across it, with a hand's shadow in a corner. */
    private fun shaded(picture: Raster, dark: Float = 0.45f): Raster {
        val w = picture.width
        val h = picture.height
        return Raster(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val hand = 1 - 0.3f * exp(-(((x - 0.85f * w) / (0.18f * w)).let { it * it } + ((y - 0.9f * h) / (0.15f * h)).let { it * it }))
            val s = (dark + (1 - dark) * x / w) * hand
            val c = picture.pixels[i]
            Raster.argb((c shr 16 and 0xFF) * s, (c shr 8 and 0xFF) * s * 0.92f, (c and 0xFF) * s * 0.78f)
        })
    }

    @Test
    fun theLightIsEvenedOut() {
        val drawn = Pages.page(OcrTest.ENGLISH, font(30f))
        val original = drawn.picture
        val evened = Cleanup.evenLight(shaded(original))
        out?.let { Pages.save(shaded(original), File(it, "light-shaded.png")); Pages.save(evened, File(it, "light-evened.png")) }
        val paper = ArrayList<Double>()
        val print = ArrayList<Double>()
        val tint = ArrayList<Double>()
        for (i in original.pixels.indices) {
            val before = lum(original.pixels[i])
            val after = evened.pixels[i]
            if (before > 250) { paper += lum(after); tint += ((after shr 16 and 0xFF) - (after and 0xFF)).toDouble() }
            if (before < 60) print += lum(after)
        }
        val mean = paper.average()
        val spread = sqrt(paper.sumOf { (it - mean) * (it - mean) } / paper.size)
        println("paper ${"%.1f".format(mean)} ± ${"%.1f".format(spread)}, print ${"%.1f".format(print.average())}, tint ${"%.1f".format(tint.average())}")
        assertTrue(mean > 240 && spread < 6, "the paper is $mean ± $spread")
        assertTrue(print.average() < 110, "the print is ${print.average()}")
        assertTrue(abs(tint.average()) < 6, "the paper is tinted by ${tint.average()}")
    }

    @Test
    fun aSpreadIsSplitAtItsFold() {
        val left = Pages.page(OcrTest.ENGLISH, font(30f)).picture
        val right = Pages.page(OcrTest.ENGLISH.lines().reversed().joinToString("\n"), font(30f)).picture
        val w = left.width + right.width
        val h = left.height
        val fold = left.width
        // the pages darken towards the fold, where they turn from the light
        val spread = Raster(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val c = if (x < fold) left[x, y] else right[x - fold, y]
            val s = 1 - 0.35f * exp(-((x - fold) / (0.03f * w)).let { it * it })
            Raster.argb((c shr 16 and 0xFF) * s, (c shr 8 and 0xFF) * s, (c and 0xFF) * s)
        })
        val found = Cleanup.gutter(shaded(spread, dark = 0.8f))
        println("fold at $fold, found at $found")
        assertTrue(found != null && abs(found - fold) <= w * 0.01, "fold at $fold, found at $found")
        val pages = Cleanup.pages(spread)
        assertEquals(2, pages.size)
        assertEquals(w, pages.sumOf { it.width })
    }

    @Test
    fun onePageIsNotSplit() {
        // upright
        assertNull(Cleanup.gutter(Pages.page(OcrTest.ENGLISH, font(30f)).picture))
        // on its side, the print running across the middle
        assertNull(Cleanup.gutter(Pages.page(OcrTest.ENGLISH, font(30f), width = 1754, height = 1240).picture))
        // on its side, blank
        assertNull(Cleanup.gutter(Raster.filled(1754, 1240, 0xFFFFFFFF.toInt())))
        assertEquals(1, Cleanup.pages(Pages.page(OcrTest.ENGLISH, font(30f)).picture).size)
    }

    private companion object {
        val out = System.getenv("BOOKLARK_OCR_OUT")?.let(::File)
    }
}
